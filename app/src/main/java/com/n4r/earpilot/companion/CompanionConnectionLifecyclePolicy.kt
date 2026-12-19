package com.n4r.earpilot.companion

internal fun shouldRestoreCompanionForA2dp(
    rememberedAddress: String?,
    eventAddress: String?,
    connected: Boolean,
    serviceEnabled: Boolean,
): Boolean =
    connected &&
        serviceEnabled &&
        !rememberedAddress.isNullOrBlank() &&
        rememberedAddress.equals(eventAddress, ignoreCase = true)

internal fun shouldRetryCompanionStartup(
    attempt: Int,
    maximumAttempts: Int,
    rememberedHeadsetAudioConnected: Boolean,
): Boolean =
    attempt < maximumAttempts && rememberedHeadsetAudioConnected

/**
 * With background work disabled the service only lives for an explicit widget or tile
 * command, so it stops after the latest attempt even when the headset is connected.
 */
internal fun shouldStopCompanionAfterAttempt(
    completedStartId: Int,
    latestStartId: Int,
    ready: Boolean,
    backgroundServiceEnabled: Boolean,
): Boolean = (!ready || !backgroundServiceEnabled) && completedStartId == latestStartId

internal fun shouldRepromoteStatusNotification(
    connectionReady: Boolean,
    statusNotificationActive: Boolean,
): Boolean = connectionReady && !statusNotificationActive
