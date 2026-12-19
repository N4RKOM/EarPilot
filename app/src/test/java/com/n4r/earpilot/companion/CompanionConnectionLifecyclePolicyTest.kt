package com.n4r.earpilot.companion

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionConnectionLifecyclePolicyTest {
    @Test
    fun `connected remembered A2DP device restores enabled companion`() {
        assertTrue(
            shouldRestoreCompanionForA2dp(
                rememberedAddress = "84:0F:2A:AC:9F:7E",
                eventAddress = "84:0f:2a:ac:9f:7e",
                connected = true,
                serviceEnabled = true,
            ),
        )
    }

    @Test
    fun `paired only or unrelated devices do not restore companion`() {
        assertFalse(shouldRestoreCompanionForA2dp("AA", "AA", connected = false, serviceEnabled = true))
        assertFalse(shouldRestoreCompanionForA2dp("AA", "BB", connected = true, serviceEnabled = true))
        assertFalse(shouldRestoreCompanionForA2dp("AA", "AA", connected = true, serviceEnabled = false))
    }

    @Test
    fun `startup retries only while remembered audio profile is really connected`() {
        assertTrue(shouldRetryCompanionStartup(attempt = 1, maximumAttempts = 3, rememberedHeadsetAudioConnected = true))
        assertFalse(shouldRetryCompanionStartup(attempt = 3, maximumAttempts = 3, rememberedHeadsetAudioConnected = true))
        assertFalse(shouldRetryCompanionStartup(attempt = 1, maximumAttempts = 3, rememberedHeadsetAudioConnected = false))
    }

    @Test
    fun `older failed start cannot stop a newer restore`() {
        assertFalse(shouldStopCompanionAfterAttempt(completedStartId = 4, latestStartId = 5, ready = false, backgroundServiceEnabled = true))
        assertTrue(shouldStopCompanionAfterAttempt(completedStartId = 5, latestStartId = 5, ready = false, backgroundServiceEnabled = true))
        assertFalse(shouldStopCompanionAfterAttempt(completedStartId = 5, latestStartId = 5, ready = true, backgroundServiceEnabled = true))
    }

    @Test
    fun `disabled background work stops after the latest command even when connected`() {
        assertTrue(shouldStopCompanionAfterAttempt(completedStartId = 5, latestStartId = 5, ready = true, backgroundServiceEnabled = false))
        assertFalse(shouldStopCompanionAfterAttempt(completedStartId = 4, latestStartId = 5, ready = true, backgroundServiceEnabled = false))
    }

    @Test
    fun `missing status notification is repromoted only for a ready connection`() {
        assertTrue(shouldRepromoteStatusNotification(connectionReady = true, statusNotificationActive = false))
        assertFalse(shouldRepromoteStatusNotification(connectionReady = false, statusNotificationActive = false))
        assertFalse(shouldRepromoteStatusNotification(connectionReady = true, statusNotificationActive = true))
    }
}
