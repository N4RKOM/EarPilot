package com.n4r.earpilot.transport

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/** Shared connection abstraction. Phase 2 writes are available only through typed repository commands. */
interface HeadsetTransport {
    val mode: TransportMode
    val state: StateFlow<TransportState>
    val events: SharedFlow<TransportEvent>
    suspend fun connect(address: String): Result<Unit>
    suspend fun disconnect()

    /** Internal transport write. The UI never receives a raw-packet sender. */
    suspend fun send(bytes: ByteArray): Result<Unit> =
        Result.failure(UnsupportedOperationException("Writes are unavailable for $mode"))

    /** BLE-only, explicit user action for subscribing to incoming characteristic values. */
    suspend fun enableNotifications(serviceUuid: UUID, characteristicUuid: UUID): Result<Unit> =
        Result.failure(UnsupportedOperationException("Notifications are unavailable for $mode"))
}
