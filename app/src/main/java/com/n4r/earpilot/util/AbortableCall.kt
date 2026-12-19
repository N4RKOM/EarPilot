package com.n4r.earpilot.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout

/**
 * Runs a blocking call that ignores thread interruption, such as `BluetoothSocket.connect()`,
 * so that a timeout or a cancellation of the caller returns at once.
 *
 * `runInterruptible` cannot do this: it waits for the blocking call to return, which for an
 * RFCOMM connect can take far longer than the timeout. Here [block] runs in [scope] and the
 * caller only waits for its result; on timeout or cancellation [abort] (for example closing
 * the socket) makes the blocking call fail, and its late result is discarded.
 *
 * Throws `TimeoutCancellationException` when [timeoutMillis] elapses.
 */
internal suspend fun <T> runAbortable(
    scope: CoroutineScope,
    timeoutMillis: Long,
    abort: () -> Unit,
    block: () -> T,
): T = withTimeout(timeoutMillis) {
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { runCatching(abort) }
        scope.launch {
            val result = runCatching(block)
            // A cancelled continuation ignores the late result.
            if (continuation.isActive) continuation.resumeWith(result)
        }
    }
}
