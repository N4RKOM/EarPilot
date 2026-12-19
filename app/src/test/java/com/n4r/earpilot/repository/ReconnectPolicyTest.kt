package com.n4r.earpilot.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectPolicyTest {
    @Test
    fun ioFailureSchedulesIncreasingRetry() {
        val first = ReconnectPolicy.decide(0, true, false, "84:0F:2A:AC:9F:7E", true, true, true)
        val third = ReconnectPolicy.decide(2, true, false, "84:0F:2A:AC:9F:7E", true, true, true)

        assertEquals(RecoveryDecision.Retry(2_000, 1), first)
        assertEquals(RecoveryDecision.Retry(10_000, 3), third)
    }

    @Test
    fun bluetoothOffWaitsInsteadOfAttemptingSocket() {
        val decision = ReconnectPolicy.decide(1, true, false, "84:0F:2A:AC:9F:7E", true, false, false)

        assertEquals(RecoveryDecision.WaitForBluetooth, decision)
    }

    @Test
    fun bluetoothOffDoesNotConsumeAnExhaustedRetryBudget() {
        val decision = ReconnectPolicy.decide(5, true, false, "84:0F:2A:AC:9F:7E", true, false, false)

        assertEquals(RecoveryDecision.WaitForBluetooth, decision)
    }

    @Test
    fun manualDisconnectNeverReconnects() {
        val decision = ReconnectPolicy.decide(0, true, true, "84:0F:2A:AC:9F:7E", true, true, true)

        assertTrue(decision is RecoveryDecision.Stop)
    }

    @Test
    fun missingPermissionOrSavedDeviceStopsRecovery() {
        assertTrue(ReconnectPolicy.decide(0, true, false, null, true, true, true) is RecoveryDecision.Stop)
        assertTrue(ReconnectPolicy.decide(0, true, false, "84:0F:2A:AC:9F:7E", false, true, true) is RecoveryDecision.Stop)
    }

    @Test
    fun retryBudgetIsFinite() {
        val decision = ReconnectPolicy.decide(5, true, false, "84:0F:2A:AC:9F:7E", true, true, true)

        assertTrue(decision is RecoveryDecision.Stop)
    }

    @Test
    fun pairedButDisconnectedHeadsetWaitsWithoutOpeningSocket() {
        val decision = ReconnectPolicy.decide(
            attempt = 5,
            autoReconnect = true,
            manualDisconnect = false,
            rememberedAddress = "84:0F:2A:AC:9F:7E",
            hasPermissions = true,
            bluetoothEnabled = true,
            headsetConnected = false,
        )

        assertEquals(RecoveryDecision.WaitForHeadset, decision)
    }

    @Test
    fun rememberedDeviceConnectionRestartsAnExhaustedRetryBudget() {
        assertTrue(
            ReconnectPolicy.shouldResumeAfterDeviceConnected(
                rememberedAddress = "84:0F:2A:AC:9F:7E",
                connectedAddress = "84:0f:2a:ac:9f:7e",
                autoReconnect = true,
                manualDisconnect = false,
                hasPermissions = true,
                alreadyReady = false,
            ),
        )
    }

    @Test
    fun unrelatedOrManualDeviceConnectionDoesNotRestartRecovery() {
        assertTrue(
            !ReconnectPolicy.shouldResumeAfterDeviceConnected(
                rememberedAddress = "84:0F:2A:AC:9F:7E",
                connectedAddress = "00:11:22:33:44:55",
                autoReconnect = true,
                manualDisconnect = false,
                hasPermissions = true,
                alreadyReady = false,
            ),
        )
        assertTrue(
            !ReconnectPolicy.shouldResumeAfterDeviceConnected(
                rememberedAddress = "84:0F:2A:AC:9F:7E",
                connectedAddress = "84:0F:2A:AC:9F:7E",
                autoReconnect = true,
                manualDisconnect = true,
                hasPermissions = true,
                alreadyReady = false,
            ),
        )
    }
}
